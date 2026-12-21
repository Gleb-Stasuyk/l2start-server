package org.l2start.bots.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class ArenaFightBoardTest {
    @Test
    void marksAreCopiedAndCleared() {
        ArenaFightBoard.clearAll();
        final ArenaFightBoard board = new ArenaFightBoard();
        assertNull(ArenaFightBoard.get(1));
        final Set<Integer> enemies = new HashSet<>(Set.of(2, 3));
        board.set(1, 77, enemies, false);
        enemies.add(4); // the caller's set is not shared
        assertEquals(Set.of(2, 3), ArenaFightBoard.get(1).enemies());
        assertFalse(ArenaFightBoard.get(1).started());
        board.set(1, 77, Set.of(2), true);
        assertTrue(ArenaFightBoard.get(1).started());
        assertFalse(ArenaFightBoard.get(1).pve());
        assertEquals(77, ArenaFightBoard.get(1).gameId());
        board.setPve(1, 9, Set.of(10, 11), true);
        assertTrue(ArenaFightBoard.get(1).pve());
        assertEquals(Set.of(10, 11), ArenaFightBoard.get(1).enemies());
        assertTrue(ArenaFightBoard.get(1).started());
        board.clear(1);
        assertNull(ArenaFightBoard.get(1));
        board.set(5, 1, Set.of(), false);
        ArenaFightBoard.clearAll();
        assertEquals(0, ArenaFightBoard.size());
    }
}
