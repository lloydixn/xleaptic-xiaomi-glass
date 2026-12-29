package io.github.xleaptic;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** ScrubData 单测：分钟 ↔ 像素、最近点吸附、时间格式化（纯数学，不依赖 Android）。 */
public class ScrubDataTest {

    @Test public void minuteAtMapsPlotToDayMinutesAndClamps() {
        assertEquals(720f, ScrubData.minuteAt(550f, 50f, 1000f), 1e-4f);  // 正好中点 → 12:00
        assertEquals(0f, ScrubData.minuteAt(50f, 50f, 1000f), 1e-4f);
        assertEquals(1440f, ScrubData.minuteAt(1050f, 50f, 1000f), 1e-4f);
        assertEquals(0f, ScrubData.minuteAt(0f, 50f, 1000f), 1e-4f);        // 左越界 clamp 0
        assertEquals(1440f, ScrubData.minuteAt(9999f, 50f, 1000f), 1e-4f); // 右越界 clamp 1440
        assertEquals(0f, ScrubData.minuteAt(100f, 50f, 0f), 1e-4f);        // 宽 0 防御
        assertEquals(ScrubData.DAY_MINUTES, 1440f, 0f);
    }

    @Test public void nearestSnapsToClosestPointByMinute() {
        List<ScrubData.Point> pts = Arrays.asList(
                new ScrubData.Point(60f, 62, "62 bpm", ""),
                new ScrubData.Point(120f, 70, "70 bpm", ""),
                new ScrubData.Point(480f, 88, "88 bpm", ""));
        assertEquals(120f, ScrubData.nearest(pts, 130f).minute, 1e-6f);
        assertEquals(60f, ScrubData.nearest(pts, 80f).minute, 1e-6f);
        assertEquals(60f, ScrubData.nearest(pts, 0f).minute, 1e-6f);       // 吸附最近点而不是首点
        assertEquals(480f, ScrubData.nearest(pts, 1439f).minute, 1e-6f);
        assertEquals(120f, ScrubData.nearest(pts, 90.1f).minute, 1e-6f);   // 刚好过中点
        assertEquals(60f, ScrubData.nearest(pts, 89.9f).minute, 1e-6f);
        // 等距时取先出现的点（稳定、确定）
        assertEquals(60f, ScrubData.nearest(pts, 90f).minute, 1e-6f);
        assertEquals("70 bpm", ScrubData.nearest(pts, 130f).text);
        assertNull(ScrubData.nearest(Collections.emptyList(), 100f));
        assertNull(ScrubData.nearest(null, 100f));
    }

    @Test public void fmtTimeFormatsMinutesAsHHmmAndClampsToLastMinute() {
        assertEquals("00:00", ScrubData.fmtTime(0f));
        assertEquals("00:01", ScrubData.fmtTime(0.6f));     // 四舍五入到整分钟
        assertEquals("09:30", ScrubData.fmtTime(570f));
        assertEquals("12:00", ScrubData.fmtTime(720f));
        assertEquals("23:59", ScrubData.fmtTime(1439f));
        assertEquals("23:59", ScrubData.fmtTime(1439.4f));
        assertEquals("23:59", ScrubData.fmtTime(1440f));    // 1440 → 防越界显示 23:59
        assertEquals("23:59", ScrubData.fmtTime(5000f));
        assertEquals("00:00", ScrubData.fmtTime(-10f));
    }

    @Test public void pointCarriesValueTextAndDetail() {
        ScrubData.Point p = new ScrubData.Point(750f, 68.5, "68.5 bpm", "心率 68.5 bpm");
        assertEquals(750f, p.minute, 0f);
        assertEquals(68.5, p.value, 1e-9);
        assertEquals("68.5 bpm", p.text);
        assertEquals("心率 68.5 bpm", p.detail);
    }
}