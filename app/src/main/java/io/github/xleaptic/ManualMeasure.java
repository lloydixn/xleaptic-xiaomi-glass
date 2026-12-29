package io.github.xleaptic;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.ManualMeasureProtocol;

/**
 * T17 UI 段：手动测量的状态模型（纯状态，不含任何协议 / 蓝牙逻辑）。
 *
 * <p>只负责界面需要呈现的四件事：逐项点亮进度、可取消、失败可重试、结果值与单位。
 * 真正的开始 / 停止请求由代码段接入后经 {@link ManualMeasurePanel.Driver} 驱动，
 * 本类不发送任何指令、不解析任何回包、不写库。
 *
 * <p>一键顺序按已确认协议 type12 应答中已确认的字段排列（心率 → HRV → 压力 → 体温）；
 * 血氧不在 type12 单包已确认字段内，未知字段不显示不猜。
 */
final class ManualMeasure {
    private ManualMeasure() {}

    /** 一键测量的已知指标顺序（type12 单包多指标：心率 / HRV / 压力 / 体温）。 */
    static final List<String> ONE_CLICK_ORDER = Collections.unmodifiableList(Arrays.asList(
            HealthMetrics.HEART_RATE, HealthMetrics.HRV, HealthMetrics.PRESSURE, HealthMetrics.TEMPERATURE));

    enum Stage { PENDING, MEASURING, DONE, FAILED, CANCELLED }

    static final class Item {
        final String metricId;
        Stage stage = Stage.PENDING;
        double value;
        String error = "";

        Item(String metricId) { this.metricId = metricId; }
    }

    /** 是否存在已确认的手动测量协议（0x69 / 0x6A type 1 / 3 / 8 / 10 / 11）。 */
    static boolean measurable(String metricId) {
        return HealthMetrics.HEART_RATE.equals(metricId)
                || HealthMetrics.HRV.equals(metricId)
                || HealthMetrics.SPO2.equals(metricId)
                || HealthMetrics.PRESSURE.equals(metricId)
                || HealthMetrics.TEMPERATURE.equals(metricId);
    }

    /** 结果单位与指标详情页保持一致：心率 bpm · HRV ms · 血氧 % · 体温 °C · 压力 分。 */
    static String unitOf(String metricId) {
        switch (metricId == null ? "" : metricId) {
            case HealthMetrics.HEART_RATE: return "bpm";
            case HealthMetrics.HRV: return "ms";
            case HealthMetrics.SPO2: return "%";
            case HealthMetrics.TEMPERATURE: return "°C";
            case HealthMetrics.PRESSURE: return "分";
            default: return "";
        }
    }

    static String formatValue(String metricId, double value) {
        switch (metricId == null ? "" : metricId) {
            case HealthMetrics.HEART_RATE:
            case HealthMetrics.PRESSURE:
                return String.valueOf(Math.round(value));
            case HealthMetrics.TEMPERATURE:
                return String.format(Locale.ROOT, "%.1f", value);
            default:
                return HealthMetrics.number(value);
        }
    }

    /** 结果值 + 单位（单位完整；无单位定义时只返回值）。 */
    static String valueText(String metricId, double value) {
        String unit = unitOf(metricId);
        String text = formatValue(metricId, value);
        return unit.isEmpty() ? text : text + " " + unit;
    }

    static String statusText(Item item) {
        if (item == null) return "";
        switch (item.stage) {
            case PENDING: return "待测";
            case MEASURING: return "测量中…";
            case DONE: return valueText(item.metricId, item.value);
            case FAILED:
                return item.error == null || item.error.isEmpty() ? "测量失败" : item.error;
            case CANCELLED: return "已取消";
            default: return "";
        }
    }

    /** 一次测量（一键多项或单项）的状态机；所有状态变更都在主线程由界面驱动。 */
    static final class Session {
        private final List<Item> items = new ArrayList<>();

        Session(List<String> metricIds) {
            for (String id : metricIds) items.add(new Item(id));
        }

        static Session oneClick() { return new Session(ONE_CLICK_ORDER); }

        static Session single(String metricId) { return new Session(Collections.singletonList(metricId)); }

        List<Item> items() { return Collections.unmodifiableList(items); }

        int total() { return items.size(); }

        int doneCount() {
            int n = 0;
            for (Item item : items) if (item.stage == Stage.DONE) n++;
            return n;
        }

        boolean running() { return current() != null; }

        /** 当前正在测量的一项（一次只点亮一项）。 */
        Item current() {
            for (Item item : items) if (item.stage == Stage.MEASURING) return item;
            return null;
        }

        Item item(String metricId) {
            for (Item item : items) if (item.metricId.equals(metricId)) return item;
            return null;
        }

        /** 下一个待测项（按顺序）。 */
        Item pending() {
            for (Item item : items) if (item.stage == Stage.PENDING) return item;
            return null;
        }

        boolean finished() { return current() == null && pending() == null; }

        /** 存在可重试项（失败或已取消）。 */
        boolean hasRetryable() {
            for (Item item : items)
                if (item.stage == Stage.FAILED || item.stage == Stage.CANCELLED) return true;
            return false;
        }

        String progressText() { return "已完成 " + doneCount() + "/" + total(); }

        /** 逐项点亮：已有测量中项或没有待测项时返回 null。 */
        Item beginNext() {
            Item next = pending();
            return next == null ? null : begin(next.metricId);
        }

        /** 点亮指定项（单项测量 / 失败重试）；并发或非待测状态返回 null。 */
        Item begin(String metricId) {
            if (running()) return null;
            Item item = item(metricId);
            if (item == null || item.stage != Stage.PENDING) return null;
            item.stage = Stage.MEASURING;
            item.error = "";
            return item;
        }

        /** 仅对测量中的项生效；取消后的迟到回调会被丢弃；0 值不得作为成功展示。 */
        void succeed(String metricId, double value) {
            Item item = item(metricId);
            if (item == null || item.stage != Stage.MEASURING) return;
            if (Double.isNaN(value) || Double.isInfinite(value) || value <= 0) {
                item.stage = Stage.FAILED;
                item.error = ManualMeasureProtocol.FAIL_MESSAGE;
                return;
            }
            item.stage = Stage.DONE;
            item.value = value;
            item.error = "";
        }

        void fail(String metricId, String error) {
            Item item = item(metricId);
            if (item == null || item.stage != Stage.MEASURING) return;
            item.stage = Stage.FAILED;
            item.error = error == null ? "" : error;
        }

        /** type12 一键成功：已确认字段写入对应项，未返回项标记失败。 */
        void succeedAll(java.util.Map<String, Double> values) {
            for (Item item : items) {
                Double value = values == null ? null : values.get(item.metricId);
                if (value != null && !value.isNaN() && !value.isInfinite() && value > 0) {
                    item.stage = Stage.DONE;
                    item.value = value;
                    item.error = "";
                } else if (item.stage == Stage.MEASURING || item.stage == Stage.PENDING) {
                    item.stage = Stage.FAILED;
                    item.error = ManualMeasureProtocol.FAIL_MESSAGE;
                }
            }
        }

        /** type12 一键失败：待测与测量中项统一标记失败。 */
        void failAll(String error) {
            for (Item item : items) {
                if (item.stage == Stage.MEASURING || item.stage == Stage.PENDING) {
                    item.stage = Stage.FAILED;
                    item.error = error == null ? "" : error;
                }
            }
        }

        /** 取消：测量中与未开始项标记为已取消，已完成 / 已失败项保持不变。 */
        void cancel() {
            for (Item item : items)
                if (item.stage == Stage.MEASURING || item.stage == Stage.PENDING) item.stage = Stage.CANCELLED;
        }

        /** 失败可重试：失败 / 已取消项回到待测并清空错误与旧值。 */
        boolean retry(String metricId) {
            Item item = item(metricId);
            if (item == null) return false;
            if (item.stage != Stage.FAILED && item.stage != Stage.CANCELLED) return false;
            item.stage = Stage.PENDING;
            item.error = "";
            item.value = 0;
            return true;
        }
    }
}
