package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;
public class DockLayoutTest {
    @Test public void endsAndMiddle() {
        assertEquals(40, DockLayout.position(0,40,240));
        assertEquals(140, DockLayout.position(50,40,240));
        assertEquals(240, DockLayout.position(100,40,240));
    }
    @Test public void shortScreensClamp() {
        assertEquals(30, DockLayout.position(0,100,30));
        assertEquals(0, DockLayout.position(100,100,-30));
    }
    @Test public void alphaAndBounds() {
        assertEquals(0,DockLayout.alpha(0));
        assertEquals(56,DockLayout.alpha(22));
        assertEquals(255,DockLayout.alpha(100));
        assertFalse(DockLayout.valid(-1));
        assertFalse(DockLayout.valid(101));
    }
}
