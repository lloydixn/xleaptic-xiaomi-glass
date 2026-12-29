package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.*;

/** EmotionFaceView 5 态静态映射：与 EmotionEngine.faceOf 输出一一对应，且神态/配色互不相同。 */
public class EmotionFaceStateTest {

    @Test public void allFacesMatchEngineConstants() {
        String[] expected = {EmotionEngine.HAPPY, EmotionEngine.CALM, EmotionEngine.NEUTRAL,
                EmotionEngine.LOW, EmotionEngine.IRRITABLE};
        assertArrayEquals(expected, EmotionFaceView.allFaces());
    }

    @Test public void fiveStatesAreDistinctInExpressionAndPalette() {
        String[] faces = EmotionFaceView.allFaces();
        Integer[] inks = new Integer[faces.length];
        int[] eyes = new int[faces.length];
        int[] mouths = new int[faces.length];
        for (int i = 0; i < faces.length; i++) {
            EmotionFaceView.FaceState st = EmotionFaceView.stateOf(faces[i]);
            inks[i] = st.ink;
            eyes[i] = st.eyes;
            mouths[i] = st.mouth;
        }
        // 五官形态组合互不相同（至少眼或嘴不同）。
        for (int i = 0; i < faces.length; i++) {
            for (int j = i + 1; j < faces.length; j++) {
                assertFalse(faces[i] + " 与 " + faces[j] + " 神态相同",
                        eyes[i] == eyes[j] && mouths[i] == mouths[j]);
            }
        }
        // 墨色至少有两组不同（开心/平静暖色 vs 低落冷蓝等）。
        boolean inkDiffers = false;
        for (int i = 1; i < inks.length; i++) if (!inks[i].equals(inks[0])) inkDiffers = true;
        assertTrue(inkDiffers);
    }

    @Test public void unknownFaceFallsBackToNeutral() {
        EmotionFaceView.FaceState neutral = EmotionFaceView.stateOf(EmotionEngine.NEUTRAL);
        assertEquals(neutral.face, EmotionFaceView.stateOf(null).face);
        assertEquals(neutral.face, EmotionFaceView.stateOf("bogus").face);
        assertEquals(neutral.ink, EmotionFaceView.colorOf(null));
    }

    @Test public void colorOfMatchesStateInk() {
        for (String face : EmotionFaceView.allFaces()) {
            assertEquals(EmotionFaceView.stateOf(face).ink, EmotionFaceView.colorOf(face));
        }
    }
}
