package io.github.xleaptic;

import org.junit.Test;

import io.github.xleaptic.protocol.Gesture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GestureSchemesTest {
    @Test public void glassesDefaultsMatchXiaoLinkContract() {
        assertEquals(GestureActions.Action.PLAY,
                GestureSchemes.defaultAction(GestureSchemes.Scene.GLASSES, Gesture.SINGLE_TAP));
        assertEquals(GestureActions.Action.GLASSES_PHOTO,
                GestureSchemes.defaultAction(GestureSchemes.Scene.GLASSES, Gesture.DOUBLE_TAP));
        assertEquals(GestureActions.Action.GLASSES_RECORD_START,
                GestureSchemes.defaultAction(GestureSchemes.Scene.GLASSES, Gesture.TRIPLE_TAP));
        assertEquals(GestureActions.Action.GLASSES_RECORD_STOP,
                GestureSchemes.defaultAction(GestureSchemes.Scene.GLASSES, Gesture.LONG_PRESS));
        assertEquals(GestureActions.Action.AUTO_SWIPE_UP,
                GestureSchemes.defaultAction(GestureSchemes.Scene.GLASSES, Gesture.SWIPE_UP));
        assertEquals(GestureActions.Action.AUTO_SWIPE_DOWN,
                GestureSchemes.defaultAction(GestureSchemes.Scene.GLASSES, Gesture.SWIPE_DOWN));
    }

    @Test public void dailyScenesHaveIndependentDefaults() {
        assertEquals(GestureActions.Action.NEXT,
                GestureSchemes.defaultAction(GestureSchemes.Scene.MUSIC, Gesture.DOUBLE_TAP));
        assertEquals(GestureActions.Action.PREVIOUS,
                GestureSchemes.defaultAction(GestureSchemes.Scene.MUSIC, Gesture.TRIPLE_TAP));
        assertEquals(GestureActions.Action.LOUDER,
                GestureSchemes.defaultAction(GestureSchemes.Scene.MUSIC, Gesture.SWIPE_UP));
        assertEquals(GestureActions.Action.QUIETER,
                GestureSchemes.defaultAction(GestureSchemes.Scene.MUSIC, Gesture.SWIPE_DOWN));

        assertEquals(GestureActions.Action.LIKE,
                GestureSchemes.defaultAction(GestureSchemes.Scene.SHORT_VIDEO, Gesture.DOUBLE_TAP));
        assertEquals(GestureActions.Action.NEXT_VIDEO,
                GestureSchemes.defaultAction(GestureSchemes.Scene.SHORT_VIDEO, Gesture.SWIPE_UP));
        assertEquals(GestureActions.Action.PREV_VIDEO,
                GestureSchemes.defaultAction(GestureSchemes.Scene.SHORT_VIDEO, Gesture.SWIPE_DOWN));
        assertEquals(GestureActions.Action.PLAY,
                GestureSchemes.defaultAction(GestureSchemes.Scene.SHORT_VIDEO, Gesture.SINGLE_TAP));
    }

    @Test public void desktopSceneAllowsAllSixGesturesToLaunchApps() {
        for (Gesture gesture : Gesture.values()) {
            assertEquals(GestureActions.Action.NONE,
                    GestureSchemes.defaultAction(GestureSchemes.Scene.DESKTOP, gesture));
        }
        boolean hasLaunch = false;
        for (GestureActions.Action action : GestureSchemes.availableActions(GestureSchemes.Scene.DESKTOP)) {
            if (action == GestureActions.Action.LAUNCH) hasLaunch = true;
            assertFalse(action == GestureActions.Action.AUTO_SWIPE_UP || action == GestureActions.Action.AUTO_SWIPE_DOWN);
        }
        assertTrue(hasLaunch);
        assertEquals(GestureSchemes.Scene.DESKTOP, GestureSchemes.sceneById("desktop"));
    }

    @Test public void autoSwipeActionsOnlyAvailableInGlassesScene() {
        assertTrue(GestureSchemes.isActionAvailable(GestureSchemes.Scene.GLASSES, GestureActions.Action.AUTO_SWIPE_UP));
        assertTrue(GestureSchemes.isActionAvailable(GestureSchemes.Scene.GLASSES, GestureActions.Action.AUTO_SWIPE_DOWN));
        assertFalse(GestureSchemes.isActionAvailable(GestureSchemes.Scene.MUSIC, GestureActions.Action.AUTO_SWIPE_UP));
        assertFalse(GestureSchemes.isActionAvailable(GestureSchemes.Scene.MUSIC, GestureActions.Action.AUTO_SWIPE_DOWN));
        assertFalse(GestureSchemes.isActionAvailable(GestureSchemes.Scene.SHORT_VIDEO, GestureActions.Action.AUTO_SWIPE_UP));
        assertFalse(GestureSchemes.isActionAvailable(GestureSchemes.Scene.SHORT_VIDEO, GestureActions.Action.AUTO_SWIPE_DOWN));

        boolean musicHasAuto = false;
        for (GestureActions.Action action : GestureSchemes.availableActions(GestureSchemes.Scene.MUSIC)) {
            if (action == GestureActions.Action.AUTO_SWIPE_UP || action == GestureActions.Action.AUTO_SWIPE_DOWN) musicHasAuto = true;
        }
        assertFalse(musicHasAuto);
        boolean shortVideoHasAuto = false;
        for (GestureActions.Action action : GestureSchemes.availableActions(GestureSchemes.Scene.SHORT_VIDEO)) {
            if (action == GestureActions.Action.AUTO_SWIPE_UP || action == GestureActions.Action.AUTO_SWIPE_DOWN) shortVideoHasAuto = true;
        }
        assertFalse(shortVideoHasAuto);
        boolean glassesHasAuto = false;
        for (GestureActions.Action action : GestureSchemes.availableActions(GestureSchemes.Scene.GLASSES)) {
            if (action == GestureActions.Action.AUTO_SWIPE_UP || action == GestureActions.Action.AUTO_SWIPE_DOWN) glassesHasAuto = true;
        }
        assertTrue(glassesHasAuto);
    }
}