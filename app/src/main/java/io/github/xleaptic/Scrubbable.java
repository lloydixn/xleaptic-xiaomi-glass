package io.github.xleaptic;

/**
 * 可横向拖动 scrub 的图表视图（v0.6）。{@link ScrubHelper} 只通过这些方法读写光标；
 * 24h 图表统一用「一天中的分钟」(0–1440) 作为横轴。
 */
interface Scrubbable {
    /** 距离给定分钟最近的吸附点；无数据返回 null。 */
    ScrubData.Point scrubbedNearest(float minute);

    /** 设置/清除游标（null 清除）。 */
    void setScrubCursor(ScrubData.Point point);

    /** 绘图区左边界（像素）。 */
    float scrubPlotLeft();

    /** 绘图区宽度（像素）。 */
    float scrubPlotWidth();

    /** 气泡锚点距视图顶部的像素高度（绘图区顶部）。 */
    default float scrubPlotTop() { return 0f; }

    /** 气泡标题前的指标名，如「心率」。 */
    String scrubLabel();

    /** true = 松手后保留游标（时间卷轴）；false = 2.5s 淡出后清除（普通图表）。 */
    boolean scrubPersist();

    /** 可选：快照多行文本（时间卷轴用）。 */
    default String scrubSnapshot(ScrubData.Point point) { return null; }

    /** 气泡圆点/游标颜色。 */
    default int scrubColor() { return Ui.PRIMARY; }
}