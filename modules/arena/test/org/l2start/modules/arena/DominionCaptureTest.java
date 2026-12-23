package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DominionCaptureTest {
    @Test
    void advantageNeedsStrictMajority() {
        assertEquals(DominionCapture.Owner.NEUTRAL, DominionCapture.advantage(0, 0));
        assertEquals(DominionCapture.Owner.NEUTRAL, DominionCapture.advantage(2, 2));
        assertEquals(DominionCapture.Owner.BLUE, DominionCapture.advantage(3, 2));
        assertEquals(DominionCapture.Owner.RED, DominionCapture.advantage(1, 4));
    }

    @Test
    void captureFillsThenFlipsOwner() {
        final DominionCapture.Point p = new DominionCapture.Point(DominionCapture.PointId.A);
        assertFalse(DominionCapture.tick(p, DominionCapture.Owner.BLUE, 5000, 10));
        assertEquals(DominionCapture.Owner.BLUE, p.capturing);
        assertTrue(p.progress > 0.4 && p.progress < 0.6);
        assertTrue(DominionCapture.tick(p, DominionCapture.Owner.BLUE, 5000, 10));
        assertEquals(DominionCapture.Owner.BLUE, p.owner);
        assertEquals(0, p.progress, 1e-9);
        // Contested: decay
        DominionCapture.tick(p, DominionCapture.Owner.NEUTRAL, 0, 10);
        p.progress = 0.8;
        p.capturing = DominionCapture.Owner.RED;
        DominionCapture.tick(p, DominionCapture.Owner.NEUTRAL, 4000, 10);
        assertTrue(p.progress < 0.8);
        // Flip to red
        p.progress = 0;
        p.capturing = DominionCapture.Owner.NEUTRAL;
        assertTrue(DominionCapture.tick(p, DominionCapture.Owner.RED, 10000, 10));
        assertEquals(DominionCapture.Owner.RED, p.owner);
    }

    @Test
    void sameOwnerAdvantageDoesNotRecapture() {
        final DominionCapture.Point p = new DominionCapture.Point(DominionCapture.PointId.B);
        p.owner = DominionCapture.Owner.BLUE;
        assertFalse(DominionCapture.tick(p, DominionCapture.Owner.BLUE, 10000, 10));
        assertEquals(0, p.progress, 1e-9);
    }

    @Test
    void centerPointScoresDouble() {
        assertEquals(10, DominionCapture.scoreFor(DominionCapture.PointId.A, 10, 2));
        assertEquals(20, DominionCapture.scoreFor(DominionCapture.PointId.B, 10, 2));
        assertEquals(10, DominionCapture.scoreFor(DominionCapture.PointId.C, 10, 2));
        final DominionCapture.Point b = new DominionCapture.Point(DominionCapture.PointId.B);
        b.owner = DominionCapture.Owner.RED;
        assertEquals(20, DominionCapture.scoreFor(b.id, 10, 2));
        assertEquals(20, DominionCapture.holdAdena(b, 10, 2));
    }

    @Test
    void radiusIsHorizontalDisk() {
        assertTrue(DominionCapture.inRadius(100, 100, 100, 100, 1));
        assertTrue(DominionCapture.inRadius(100, 100, 130, 100, 30));
        assertFalse(DominionCapture.inRadius(100, 100, 131, 100, 30));
        assertFalse(DominionCapture.inRadius(0, 0, 0, 0, 0));
    }

    @Test
    void ownerKeyForTitles() {
        assertEquals("neutral", DominionCapture.ownerKey(DominionCapture.Owner.NEUTRAL));
        assertEquals("blue", DominionCapture.ownerKey(DominionCapture.Owner.BLUE));
        assertEquals("red", DominionCapture.ownerKey(DominionCapture.Owner.RED));
    }
}
